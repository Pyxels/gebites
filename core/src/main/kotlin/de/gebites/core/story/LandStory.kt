package de.gebites.core.story

import de.gebites.core.api.ClaimDto
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.score.Aging
import de.gebites.core.score.AgingState
import de.gebites.core.score.GroupBonus
import de.gebites.core.score.StealBonus
import de.gebites.core.territory.Holding
import de.gebites.core.territory.LandPiece
import de.gebites.core.territory.OwnerSet
import de.gebites.core.territory.Territory
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.MultiPolygon
import org.locationtech.jts.geom.Polygon

/** The story card lists at most this many earlier holders. */
const val STORY_PREVIOUS_MAX = 5

/** Earlier holdings shorter than this are folded into the next when it includes their owners (see [foldBriefHoldings]). */
const val BRIEF_HOLDING_MS = 10 * 60_000L

/** An earlier holder of tapped land: [owners] from [fromMs] until [untilMs]. */
data class StoryHolder(
    val owners: OwnerSet,
    val fromMs: Long,
    val untilMs: Long,
)

/**
 * The story of a tapped piece of land as the claim log tells it: its [owners] since [sinceMs], the [claim] of the
 * piece under the finger, the newest claim of theirs there (null when the log does not have it; [claimer] then is the
 * first owner), with the land it claimed
 * ([claimM2], null when its effect is not known) and whether it closed a run's loop by hand ([closedByHand], rule
 * 21), the earlier holders ([previous], newest first, at most [STORY_PREVIOUS_MAX], and [moreEarlier] beyond them),
 * and the [selection]: the part of that claim's land the holders still hold, around the point tapped.
 *
 * What the land earns: its [aging] (rule 30) by that claim (null when not asked for at a time, or no piece covers the
 * point), the [groupBonusPercent] (rule 31) of its [runners] (the co-owners, 1 for solo
 * land), and the steal bonus that claim paid ([stealPoints], rule 32) for the land it took from [stealFrom] (player
 * ids, most first).
 */
data class LandStory(
    val owners: OwnerSet,
    val sinceMs: Long,
    val claim: ClaimDto?,
    val claimer: String,
    val claimM2: Double?,
    val closedByHand: Boolean,
    val previous: List<StoryHolder>,
    val moreEarlier: Int,
    val selection: MultiPolygon,
    val aging: AgingState? = null,
    val groupBonusPercent: Int = 0,
    val runners: Int = owners.ids.size,
    val stealPoints: Double = 0.0,
    val stealFrom: List<String> = emptyList(),
)

/**
 * The story of the point ([lon], [lat]) from its [holdings] (see [de.gebites.core.territory.WorldHistory.pointHistory]),
 * with the claims of [claims] and the land [shown] on the map; null when nobody holds the point. The holdings are
 * folded first ([foldBriefHoldings]). The claim, "since" and what the land earns are those of the claim of the piece
 * under the finger ([Territory.pieceAt]; the claim that began the holding when none is known), the earlier holders
 * those of the holdings. Its aging is that at [atMs] (none without).
 */
fun landStoryOf(
    holdings: List<Holding>,
    claims: ClaimState,
    shown: Territory,
    lon: Double,
    lat: Double,
    atMs: Long? = null,
): LandStory? {
    val folded = foldBriefHoldings(holdings)
    val current = folded.lastOrNull() ?: return null
    // The claim of the piece under the finger, else the one that began the holding
    val landPiece = shown.pieceAt(lon, lat, current.owners)
    val seq = landPiece?.seq ?: current.fromSeq
    val claim = claims.claimsBySeq[seq]
    val earlier = folded.dropLast(1).asReversed()
    val piece = componentAt(shown.byOwner[current.owners], lon, lat)
    val effect = claims.effects[seq]
    val stolen = effect?.stolenM2 ?: 0.0
    return LandStory(
        owners = current.owners,
        sinceMs = landPiece?.fromMs ?: current.fromMs,
        claim = claim,
        claimer = claim?.playerId ?: current.owners.ids.first(),
        claimM2 = effect?.claimM2,
        closedByHand = claim?.closing == true,
        previous =
            earlier.take(STORY_PREVIOUS_MAX).map {
                StoryHolder(it.owners, it.fromMs, it.untilMs ?: current.fromMs)
            },
        moreEarlier = (earlier.size - STORY_PREVIOUS_MAX).coerceAtLeast(0),
        selection = claimPartOf(piece, landPiece, claim, lon, lat),
        aging = if (atMs != null && landPiece != null) Aging.stateOf(landPiece.fromMs, atMs) else null,
        groupBonusPercent = GroupBonus.percent(current.owners.ids.size),
        runners = current.owners.ids.size,
        stealPoints = if (claim != null) StealBonus.points(stolen) else 0.0,
        stealFrom =
            effect
                ?.stolenFrom
                ?.entries
                ?.sortedByDescending { it.value }
                ?.map { it.key }
                .orEmpty(),
    )
}

/**
 * The part of [claim]'s land within the tapped [piece] of the holders' land, around the point: its loop, and the
 * strips it took by rule 33 when [landPiece] is the claim's; the whole piece when there is no claim, the overlay
 * fails, or the point falls just outside the claim's part (rounding at its border).
 */
private fun claimPartOf(
    piece: MultiPolygon,
    landPiece: LandPiece?,
    claim: ClaimDto?,
    lon: Double,
    lat: Double,
): MultiPolygon {
    if (piece.isEmpty || claim == null) return piece
    val part =
        runCatching {
            val loop = GeoCodec.fromCoords(claim.coordinates)
            val land = if (landPiece != null && landPiece.seq == claim.seq) Geo.union(loop, landPiece.land) else loop
            componentAt(Geo.intersection(land, piece), lon, lat)
        }.getOrNull()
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

/** The polygon of [land] that covers the point, alone; empty when none does. */
fun componentAt(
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
