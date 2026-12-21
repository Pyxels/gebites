package de.gebites.core.territory

import de.gebites.core.score.Aging
import org.locationtech.jts.geom.MultiPolygon

/**
 * The newest claims not shown yet whose land can stamp in at once on the map (Look > Motion); older ones just show.
 * The server sends the web app as many, so both apps stamp the same claims.
 */
const val MAX_STAMPS = 50

/** Between the stamps of one batch, newest last. */
const val STAMP_STAGGER_MS = 150L

/**
 * The land of claim [seq] that [owners] still hold, as the map stamps it in (Look > Motion): [land] of [areaM2],
 * earning [agingPercent] (rule 30), so its look is the one the map draws for it.
 */
class FreshLand(
    val seq: Long,
    val owners: OwnerSet,
    val land: MultiPolygon,
    val areaM2: Double,
    val agingPercent: Int,
)

/**
 * The land of the claims after [afterSeq] as it survives in [territory] at [atMs], one entry per claim and owners, the
 * oldest first, at most the newest [limit]: what the map has not shown yet (Look > Motion). Pieces under
 * [SMALL_PIECE_M2] (a strip left by re-running a loop) draw as part of other land and are left out. Pure: the phone and
 * the server stamp the same land.
 */
fun freshLandOf(
    territory: Territory,
    afterSeq: Long,
    atMs: Long,
    limit: Int = Int.MAX_VALUE,
): List<FreshLand> =
    territory.pieces
        .asSequence()
        .filter { it.seq > afterSeq && it.areaM2 >= SMALL_PIECE_M2 && !it.land.isEmpty }
        .sortedWith(compareBy<LandPiece> { it.seq }.thenBy { it.owners })
        .toList()
        .takeLast(limit)
        .map { FreshLand(it.seq, it.owners, it.land, it.areaM2, Aging.stateOf(it.fromMs, atMs).percent) }

/** The newest claim of [territory] that still holds land, -1 with none: how far the map has shown it once it did. */
fun newestPieceSeq(territory: Territory): Long = territory.pieces.maxOfOrNull { it.seq } ?: -1
