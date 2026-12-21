package de.gebites.core.territory

import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.score.Aging
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.Geometry
import org.locationtech.jts.geom.MultiPolygon
import java.util.TreeMap

/**
 * The newest claims not shown yet whose land can stamp in or change hands at once on the map (Look > Motion); older
 * ones just show. The server sends the web app as many, so both apps move the same claims.
 */
const val MAX_STAMPS = 50

/** Between the claims of one batch, newest last: all land of one claim moves at once. */
const val STAMP_STAGGER_MS = 150L

/**
 * The land of claim [seq] that [owners] still hold, as the map shows it coming (Look > Motion): [land] of [areaM2],
 * earning [agingPercent] (rule 30), so its look is the one the map draws for it. With [from] it is land the claim took
 * from others: it changes hands, fading from the look of [from] (as the map last showed it, earning
 * [fromAgingPercent], with their badges [fromBadges] inside it) to its own. Without, it stamps in.
 */
class FreshLand(
    val seq: Long,
    val owners: OwnerSet,
    val land: MultiPolygon,
    val areaM2: Double,
    val agingPercent: Int,
    val from: OwnerSet? = null,
    val fromAgingPercent: Int = 100,
    val fromBadges: List<BadgePoint> = emptyList(),
)

/**
 * The land of the claims after [afterSeq] as it survives in [territory] at [atMs], one entry per claim and owners, the
 * oldest first, of the newest [limit] claims: what the map has not shown yet (Look > Motion). Pieces under
 * [SMALL_PIECE_M2] (a strip left by re-running a loop) draw as part of other land and are left out.
 *
 * With [before], the land as the map last showed it (see [freshBefore]), a claim's land that others held there splits
 * off by its previous owners (and their aging step): each part of at least [SMALL_PIECE_M2] changes hands, the rest
 * (land nobody held, land of the same owners re-run) stamps in when it is at least that large. Pure: the phone and the
 * server move the same land.
 */
fun freshLandOf(
    territory: Territory,
    afterSeq: Long,
    atMs: Long,
    limit: Int = Int.MAX_VALUE,
    before: Territory? = null,
): List<FreshLand> {
    // Pieces come by claim, then by owners
    val pieces = territory.pieces.filter { it.seq > afterSeq && isStampable(it) }
    val seqs =
        pieces
            .map { it.seq }
            .distinct()
            .takeLast(limit)
            .toHashSet()
    val shown = pieces.filter { it.seq in seqs }
    val stamp = { p: LandPiece, land: MultiPolygon, area: Double ->
        FreshLand(p.seq, p.owners, land, area, Aging.stateOf(p.fromMs, atMs).percent)
    }
    if (before == null) return shown.map { stamp(it, it.land, it.areaM2) }
    val out = ArrayList<FreshLand>()
    for (p in shown) {
        val changes = changesOf(p, before, atMs)
        if (changes.isEmpty()) {
            out += stamp(p, p.land, p.areaM2)
            continue
        }
        for ((key, land) in changes) {
            out +=
                FreshLand(
                    p.seq,
                    p.owners,
                    land,
                    Areas.m2(land),
                    Aging.stateOf(p.fromMs, atMs).percent,
                    key.first,
                    key.second,
                )
        }
        val rest = Geo.difference(p.land, Geo.unionAll(changes.values.toList()))
        val restM2 = Areas.m2(rest)
        if (restM2 >= SMALL_PIECE_M2) out += stamp(p, rest, restM2)
    }
    return withBadges(out, before)
}

/**
 * The land of piece [p] that others held in [before], by those owners and the aging step of their land at [atMs]:
 * only parts of at least [SMALL_PIECE_M2].
 */
private fun changesOf(
    p: LandPiece,
    before: Territory,
    atMs: Long,
): Map<Pair<OwnerSet, Int>, MultiPolygon> {
    val env = p.land.envelopeInternal
    val cuts = TreeMap<Pair<OwnerSet, Int>, MutableList<Geometry>>(compareBy({ it.first }, { it.second }))
    for (b in before.pieces) {
        if (b.owners == p.owners || !b.land.envelopeInternal.intersects(env)) continue
        val cut = Geo.intersection(p.land, b.land)
        if (cut.isEmpty) continue
        cuts.getOrPut(b.owners to Aging.stateOf(b.fromMs, atMs).percent) { ArrayList() } += cut
    }
    val out = LinkedHashMap<Pair<OwnerSet, Int>, MultiPolygon>()
    for ((key, parts) in cuts) {
        val land = if (parts.size == 1) parts[0] as MultiPolygon else Geo.unionAll(parts)
        if (Areas.m2(land) >= SMALL_PIECE_M2) out[key] = land
    }
    return out
}

/** [lands] with the badges of [before]'s owners inside the land they lose, only those owners' badges worked out. */
private fun withBadges(
    lands: List<FreshLand>,
    before: Territory,
): List<FreshLand> {
    val from = lands.mapNotNullTo(HashSet()) { it.from }
    if (from.isEmpty()) return lands
    val badges = before.badgePoints(only = from).groupBy { it.owners }
    return lands.map { l ->
        val mine = l.from?.let { badges[it] }.orEmpty()
        val env = l.land.envelopeInternal
        val inside =
            mine.filter {
                env.covers(it.lon, it.lat) && l.land.covers(Geo.FACTORY.createPoint(Coordinate(it.lon, it.lat)))
            }
        if (inside.isEmpty()) {
            l
        } else {
            FreshLand(
                l.seq,
                l.owners,
                l.land,
                l.areaM2,
                l.agingPercent,
                l.from,
                l.fromAgingPercent,
                inside,
            )
        }
    }
}

/**
 * The land as the map last showed it, once it showed claim [since] (Look > Motion): [history] up to there. Null when
 * [history] does not reach the newest claim of [territory] (not loaded yet, or another log): then land only stamps in.
 * Null too when no land of [territory] would stamp in after [since] ([freshLandOf] has nothing to split), so the
 * history is not replayed for nothing.
 */
fun freshBefore(
    history: WorldHistory,
    territory: Territory,
    since: Long,
): Territory? {
    if (history.size == 0 || since < 0) return null
    if (history.seqAt(history.size - 1) < newestPieceSeq(territory)) return null
    if (territory.pieces.none { it.seq > since && isStampable(it) }) return null
    return history.territoryAt(history.countUpTo(since))
}

/** Whether [piece] is large enough to stamp in on its own: [SMALL_PIECE_M2] or more. */
private fun isStampable(piece: LandPiece): Boolean = piece.areaM2 >= SMALL_PIECE_M2 && !piece.land.isEmpty

/** The newest claim of [territory] that still holds land, -1 with none: how far the map has shown it once it did. */
fun newestPieceSeq(territory: Territory): Long = territory.pieces.maxOfOrNull { it.seq } ?: -1
