package de.gebites.core.territory

import de.gebites.core.geo.Geo
import de.gebites.core.score.Aging
import org.locationtech.jts.geom.Envelope
import org.locationtech.jts.geom.MultiPolygon

/** A piece of land under this draws as part of the same owners' land next to it (Look > Land): 0.1 ha. */
const val SMALL_PIECE_M2 = 1_000.0

/** Land this near (in degrees, about 1 cm) counts as touching: the pieces of a territory share their borders. */
private const val TOUCH_DEGREES = 1e-7

/**
 * Land as the map draws it (Look > Land): the [land] of [owners] whose claims are in the same aging step, earning
 * [agingPercent] (rule 30), of [areaM2]; [lastGainSeq] is its newest claim's seq (the higher draws on top where lands
 * meet).
 */
class MapLand(
    val owners: OwnerSet,
    val land: MultiPolygon,
    val areaM2: Double,
    val lastGainSeq: Long,
    val agingPercent: Int,
)

/**
 * The land of [territory] as the map draws it at [atMs] (Look > Land): one entry per owner set and aging step, the
 * claims' pieces ([Territory.pieces]) of the same owners in the same step together, so a border shows only where
 * claims are in different steps. A piece under [SMALL_PIECE_M2] (a strip left by re-running a loop) draws as part of
 * the largest piece of the same owners it touches, in that one's step; with none it goes by its own. In the order of
 * their newest claims. Pure: the phone and the server draw the same.
 */
fun mapLandsOf(
    territory: Territory,
    atMs: Long,
): List<MapLand> {
    val pieces = territory.pieces.filter { !it.land.isEmpty }
    val hosts = hostsOf(pieces)
    val percentOf = HashMap<LandPiece, Int>()
    for (p in pieces) percentOf[p] = Aging.stateOf((hosts[p] ?: p).fromMs, atMs).percent
    val groups = pieces.groupBy { it.owners to percentOf.getValue(it) }
    // Owners whose land is all in one step: their land as the territory keeps it, no union needed
    val oneStep =
        groups.keys
            .groupingBy { it.first }
            .eachCount()
            .filterValues { it == 1 }
            .keys
    return groups
        .map { (key, group) ->
            val whole = if (key.first in oneStep) territory.byOwner[key.first] else null
            MapLand(
                owners = key.first,
                land = group.singleOrNull()?.land ?: whole ?: Geo.unionAll(group.map { it.land }),
                areaM2 = group.sumOf { it.areaM2 },
                lastGainSeq = group.maxOf { it.seq },
                agingPercent = key.second,
            )
        }.sortedBy { it.lastGainSeq }
}

/**
 * The piece each piece of [of] under [SMALL_PIECE_M2] draws with (Look > Land): the largest piece of [pieces] of at
 * least that size of the same owners it touches; small pieces touching none are left out, as are the large ones.
 */
internal fun hostsOf(
    pieces: Collection<LandPiece>,
    of: Collection<LandPiece> = pieces,
): Map<LandPiece, LandPiece> {
    val large = pieces.filter { it.areaM2 >= SMALL_PIECE_M2 && !it.land.isEmpty }
    val out = HashMap<LandPiece, LandPiece>()
    for (p in of) {
        if (p.areaM2 >= SMALL_PIECE_M2 || p.land.isEmpty) continue
        val near = Envelope(p.land.envelopeInternal).apply { expandBy(TOUCH_DEGREES) }
        large
            .filter {
                it.owners == p.owners && it.land.envelopeInternal.intersects(near) &&
                    it.land.isWithinDistance(p.land, TOUCH_DEGREES)
            }.maxByOrNull { it.areaM2 }
            ?.let { out[p] = it }
    }
    return out
}

/** What the land of [territory] earns at [atMs], one percent per piece: when it changes, so do [mapLandsOf]. */
fun agingStepsOf(
    territory: Territory,
    atMs: Long,
): List<Int> = territory.pieces.map { Aging.stateOf(it.fromMs, atMs).percent }

/** A hash of [agingStepsOf]. */
fun agingKeyOf(
    territory: Territory,
    atMs: Long,
): Int = agingStepsOf(territory, atMs).hashCode()

/** The next time after [atMs] at which a piece of [territory] steps down (rule 30), null when none will. */
fun nextAgingStepMs(
    territory: Territory,
    atMs: Long,
): Long? =
    territory.pieces
        .mapNotNull { piece -> Aging.stateOf(piece.fromMs, atMs).nextAtMs?.takeIf { it > atMs } }
        .minOrNull()
