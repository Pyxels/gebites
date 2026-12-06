package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.run.ClaimState
import de.gebites.core.RecordedRun
import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.territory.Holding
import de.gebites.core.territory.OwnerSet
import de.gebites.core.territory.Territory
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.MultiPolygon
import org.locationtech.jts.geom.Polygon

/** The story card lists at most this many earlier holders. */
const val STORY_PREVIOUS_MAX = 5

/**
 * The story of a tapped piece of land: its [owners] since [sinceMs], the [run] that began their holding, the earlier
 * holders ([previous], newest first, and [moreEarlier] beyond them), and the [selection]: the land component tapped.
 * [pending]: the land of my run not uploaded yet (a preview); the holders on the map then count as earlier ones.
 */
@Immutable
data class LandStoryUi(
    val owners: OwnerGroupUi,
    val sinceMs: Long,
    val run: StoryRunUi,
    val previous: List<StoryHolderUi>,
    val moreEarlier: Int,
    val selection: MultiPolygon,
    val pending: Boolean = false,
)

/**
 * The run that took the land: its [claimer], when, the claim's area, and for a run saved on this phone its distance
 * and id (for "Open run"); the phone knows neither for other players' runs.
 */
@Immutable
data class StoryRunUi(
    val claimer: OwnerUi,
    val atMs: Long,
    val claimM2: Double,
    val distanceM: Double?,
    val myRunId: String?,
)

/** An earlier holder of the land, from [fromMs] until [untilMs] (null: still on the map, under my pending run). */
@Immutable
data class StoryHolderUi(
    val owners: OwnerGroupUi,
    val fromMs: Long,
    val untilMs: Long?,
)

/**
 * The story of the point ([lon], [lat]) from its [holdings] (see [de.gebites.core.territory.WorldHistory.pointHistory]),
 * with the claims of [claims], this phone's [runs] and the land [shown] on the map; null when nobody holds the point.
 * The land of my runs not uploaded yet ([pending], each with its claim) comes first: the newest that covers the point.
 */
fun buildLandStory(
    holdings: List<Holding>,
    claims: ClaimState,
    runs: List<RecordedRun>,
    owners: Owners,
    shown: Territory,
    lon: Double,
    lat: Double,
    pending: List<Pair<RecordedRun, MultiPolygon>> = emptyList(),
): LandStoryUi? {
    pendingStory(holdings, owners, pending, lon, lat)?.let { return it }
    val current = holdings.lastOrNull() ?: return null
    val claim = claims.claimsBySeq[current.fromSeq]
    val claimer = claim?.playerId ?: current.owners.ids.first()
    val mine = claim != null && claimer == owners.meId
    val run = if (mine) runs.firstOrNull { it.id == claim.runId } else null
    val earlier = holdings.dropLast(1).asReversed()
    return LandStoryUi(
        owners = owners.resolveGroup(current.owners),
        sinceMs = current.fromMs,
        run =
            StoryRunUi(
                claimer = owners.resolve(claimer),
                atMs = current.fromMs,
                claimM2 = claims.effects[current.fromSeq]?.claimM2 ?: 0.0,
                distanceM = run?.distanceM,
                myRunId = run?.id,
            ),
        previous =
            earlier.take(STORY_PREVIOUS_MAX).map {
                StoryHolderUi(owners.resolveGroup(it.owners), it.fromMs, it.untilMs ?: current.fromMs)
            },
        moreEarlier = (earlier.size - STORY_PREVIOUS_MAX).coerceAtLeast(0),
        selection = componentAt(shown.byOwner[current.owners], lon, lat),
    )
}

/** The story of my newest pending run whose land covers the point, or null. */
private fun pendingStory(
    holdings: List<Holding>,
    owners: Owners,
    pending: List<Pair<RecordedRun, MultiPolygon>>,
    lon: Double,
    lat: Double,
): LandStoryUi? {
    val me = owners.meId ?: return null
    val (run, land, selection) =
        pending
            .sortedByDescending { it.first.startedAtMs }
            .firstNotNullOfOrNull { (run, land) ->
                componentAt(land, lon, lat).takeUnless { it.isEmpty }?.let { Triple(run, land, it) }
            } ?: return null
    val earlier = holdings.asReversed()
    return LandStoryUi(
        owners = owners.resolveGroup(OwnerSet.solo(me)),
        sinceMs = run.endedAtMs,
        run = StoryRunUi(owners.resolve(me), run.startedAtMs, Areas.m2(land), run.distanceM, run.id),
        previous =
            earlier.take(STORY_PREVIOUS_MAX).map {
                StoryHolderUi(owners.resolveGroup(it.owners), it.fromMs, it.untilMs)
            },
        moreEarlier = (earlier.size - STORY_PREVIOUS_MAX).coerceAtLeast(0),
        selection = selection,
        pending = true,
    )
}

/** The polygon of [land] that covers the point, alone; empty when none does. */
private fun componentAt(
    land: MultiPolygon?,
    lon: Double,
    lat: Double,
): MultiPolygon {
    if (land == null) return Geo.EMPTY
    val pt = Geo.FACTORY.createPoint(Coordinate(lon, lat))
    val hit =
        (0 until land.numGeometries)
            .map { land.getGeometryN(it) as Polygon }
            .firstOrNull { it.envelopeInternal.covers(lon, lat) && it.covers(pt) } ?: return Geo.EMPTY
    return Geo.FACTORY.createMultiPolygon(arrayOf(hit))
}
