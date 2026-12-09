package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.run.ClaimState
import de.gebites.core.RecordedRun
import de.gebites.core.api.ClaimDto
import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.territory.Holding
import de.gebites.core.territory.OwnerSet
import de.gebites.core.territory.Territory
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.MultiPolygon
import org.locationtech.jts.geom.Polygon

/** The story card lists at most this many earlier holders. */
const val STORY_PREVIOUS_MAX = 5

/** Earlier holdings shorter than this are folded into the next when it includes their owners (see [foldBriefHoldings]). */
const val BRIEF_HOLDING_MS = 10 * 60_000L

/**
 * The story of a tapped piece of land: its [owners] since [sinceMs], the [run] that began their holding, the earlier
 * holders ([previous], newest first, and [moreEarlier] beyond them), and the [selection]: the part of that run's land
 * the holders still hold, around the point tapped.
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
 * The run that took the land: its [claimer], when, the claim's area, for a run saved on this phone its id (for
 * "Open run"), and whether the claim was a run's loop closed by hand.
 */
@Immutable
data class StoryRunUi(
    val claimer: OwnerUi,
    val atMs: Long,
    /** Null when the claim's effect is not known here (the amount is not shown). */
    val claimM2: Double?,
    val myRunId: String?,
    /** The claim closed the run's loop by hand (rule 21): the land its line back added. */
    val closedByHand: Boolean = false,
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
    // Folded first, so "since", the run and the earlier holders all tell the same story
    val folded = foldBriefHoldings(holdings)
    val current = folded.lastOrNull() ?: return null
    val claim = claims.claimsBySeq[current.fromSeq]
    val claimer = claim?.playerId ?: current.owners.ids.first()
    val mine = claim != null && claimer == owners.meId
    val run = if (mine) runs.firstOrNull { it.id == claim.runId } else null
    val earlier = folded.dropLast(1).asReversed()
    val piece = componentAt(shown.byOwner[current.owners], lon, lat)
    return LandStoryUi(
        owners = owners.resolveGroup(current.owners),
        sinceMs = current.fromMs,
        run =
            StoryRunUi(
                claimer = owners.resolve(claimer),
                atMs = current.fromMs,
                claimM2 = claims.effects[current.fromSeq]?.claimM2,
                myRunId = run?.id,
                closedByHand = claim?.closing == true,
            ),
        previous =
            earlier.take(STORY_PREVIOUS_MAX).map {
                StoryHolderUi(owners.resolveGroup(it.owners), it.fromMs, it.untilMs ?: current.fromMs)
            },
        moreEarlier = (earlier.size - STORY_PREVIOUS_MAX).coerceAtLeast(0),
        selection = claimPartOf(piece, claim, lon, lat),
    )
}

/**
 * The part of [claim]'s land within the tapped [piece] of the holders' land, around the point; the whole piece when
 * there is no claim, the overlay fails, or the point falls just outside the claim's part (rounding at its border).
 */
private fun claimPartOf(
    piece: MultiPolygon,
    claim: ClaimDto?,
    lon: Double,
    lat: Double,
): MultiPolygon {
    if (piece.isEmpty || claim == null) return piece
    val part =
        runCatching { componentAt(Geo.intersection(GeoCodec.fromCoords(claim.coordinates), piece), lon, lat) }
            .getOrNull()
    return part?.takeUnless { it.isEmpty } ?: piece
}

/**
 * [holdings] without the brief ones: an earlier holding shorter than [BRIEF_HOLDING_MS] whose next holders include
 * all its owners (the same runner with partners, or a joint group) is no real change of hands but two uploads close
 * together, so it goes. The last holding always stays; equal holders that end up next to each other become one.
 */
fun foldBriefHoldings(holdings: List<Holding>): List<Holding> {
    val kept =
        holdings.filterIndexed { i, h ->
            val next = holdings.getOrNull(i + 1) ?: return@filterIndexed true
            val until = h.untilMs ?: next.fromMs
            !(until - h.fromMs < BRIEF_HOLDING_MS && h.owners.ids.all { it in next.owners })
        }
    val out = ArrayList<Holding>()
    for (h in kept) {
        val last = out.lastOrNull()
        if (last != null && last.owners == h.owners) {
            out[out.size - 1] = last.copy(lastSeq = h.lastSeq, untilSeq = h.untilSeq, untilMs = h.untilMs)
        } else {
            out += h
        }
    }
    return out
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
    val earlier = foldBriefHoldings(holdings).asReversed()
    return LandStoryUi(
        owners = owners.resolveGroup(OwnerSet.solo(me)),
        sinceMs = run.endedAtMs,
        run = StoryRunUi(owners.resolve(me), run.startedAtMs, Areas.m2(land), run.id),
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
