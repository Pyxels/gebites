package de.gebites.core.territory

import de.gebites.core.geo.Geo
import de.gebites.core.score.Aging
import de.gebites.core.score.MS_PER_MINUTE
import org.locationtech.jts.geom.Envelope
import org.locationtech.jts.geom.LineString
import org.locationtech.jts.geom.MultiLineString
import org.locationtech.jts.geom.MultiPolygon
import org.locationtech.jts.geom.util.LinearComponentExtracter
import org.locationtech.jts.operation.buffer.BufferOp
import org.locationtech.jts.operation.linemerge.LineMerger
import org.locationtech.jts.operation.overlayng.OverlayNG

/** How near (in degrees, about 10 cm) the border of aged land runs along fresher land for its border to it. */
private const val EDGE_DEGREES = 1e-6

/**
 * Land of [owners] that went from earning [fromPercent] to [toPercent] (rule 30) since the map last showed it, as the
 * map fades it to its lighter fill (Look > Motion): [land], and [edge] the border between it and fresher land of the
 * same owners that the map did not draw before and draws in now.
 */
class AgedLand(
    val owners: OwnerSet,
    val land: MultiPolygon,
    val fromPercent: Int,
    val toPercent: Int,
    val edge: MultiLineString,
)

/**
 * How far back a mark fades from, at most: [Aging.STEP_PERCENTS] steps (120 days). All land the map showed before then
 * is at [Aging.FLOOR_PERCENT] by now, so an older mark (an app not opened for months) fades from the look of then.
 */
val AGED_BACK_MS: Long = Aging.STEP_PERCENTS.size * Aging.STEP_MINUTES * MS_PER_MINUTE

/**
 * The mark [agedLandOf] fades from at [atMs] for one the map set at [sinceMs]: that, or [AGED_BACK_MS] before the
 * minute of [atMs] when older, so marks that old fade alike (and share a tag).
 */
fun agedSinceOf(
    sinceMs: Long,
    atMs: Long,
): Long = maxOf(sinceMs, Math.floorDiv(atMs, MS_PER_MINUTE) * MS_PER_MINUTE - AGED_BACK_MS)

/**
 * The land of [territory] whose aging step (rule 30) at [atMs] differs from the one at [sinceMs] (when the map last
 * showed it, at most [AGED_BACK_MS] back: [agedSinceOf]), one entry per owners and pair of steps, the land unioned, the
 * most aged first. Only claims the map showed then ([LandPiece.fromMs] up to the mark; newer ones stamp in instead). A
 * piece under [SMALL_PIECE_M2] (a strip left by re-running a loop) ages in the step of the piece it draws with
 * ([mapLandsOf]), as part of its land. Each comes with the border to the same owners' land that was in its step at the
 * mark and is fresher at [atMs]: the border that shows now and did not before. With [bounds], only land whose envelope
 * meets them (the part of the map in view). Pure: the phone and the server fade the same land.
 */
fun agedLandOf(
    territory: Territory,
    sinceMs: Long,
    atMs: Long,
    bounds: Envelope? = null,
): List<AgedLand> = agedLandOf(territory.pieces, sinceMs, atMs, bounds)

/** [agedLandOf] of a territory's [pieces] ([Territory.pieces], taken while it does not change). */
fun agedLandOf(
    pieces: Collection<LandPiece>,
    sinceMs: Long,
    atMs: Long,
    bounds: Envelope? = null,
): List<AgedLand> {
    val since = agedSinceOf(sinceMs, atMs)
    if (atMs <= since || !anyStepsBetween(pieces, since, atMs)) return emptyList()
    val shown =
        pieces.filter {
            it.fromMs <= since && !it.land.isEmpty && (bounds == null || it.land.envelopeInternal.intersects(bounds))
        }
    // A strip ages with the piece it draws with, as the map draws it (a strip touching none by its own claim)
    val hosts = hostsOf(pieces, shown.filter { it.areaM2 < SMALL_PIECE_M2 })
    val before = HashMap<LandPiece, Int>()
    val after = HashMap<LandPiece, Int>()
    for (p in shown) {
        val from = (hosts[p] ?: p).fromMs
        before[p] = Aging.stateOf(from, since).percent
        after[p] = Aging.stateOf(from, atMs).percent
    }
    return shown
        .filter { before.getValue(it) != after.getValue(it) }
        .groupBy { Triple(it.owners, before.getValue(it), after.getValue(it)) }
        .map { (key, group) ->
            val (owners, from, to) = key
            val land = group.singleOrNull()?.land ?: Geo.unionAll(group.map { it.land })
            val near = group.map { Envelope(it.land.envelopeInternal).apply { expandBy(EDGE_DEGREES) } }
            // Fresher land that touches a piece of the group, piece by piece (a group may be spread far apart)
            val fresher =
                shown.filter { f ->
                    f.owners == owners && before.getValue(f) == from && after.getValue(f) > to &&
                        group.indices.any { i ->
                            near[i].intersects(f.land.envelopeInternal) &&
                                group[i].land.isWithinDistance(f.land, EDGE_DEGREES)
                        }
                }
            AgedLand(owners, land, from, to, edgeOf(land, fresher.map { it.land }))
        }.sortedWith(compareBy<AgedLand> { it.toPercent }.thenBy { it.owners })
}

/**
 * Whether land claimed when any of [pieces] was is in another aging step at [atMs] than at [sinceMs]: when not, no
 * piece (nor a strip aging with its host, itself one of them) changed step, so [agedLandOf] has nothing to fade and
 * skips the geometry. Each claim minute is looked at once.
 */
internal fun anyStepsBetween(
    pieces: Collection<LandPiece>,
    sinceMs: Long,
    atMs: Long,
): Boolean {
    val seen = HashSet<Long>()
    for (p in pieces) {
        if (!seen.add(Math.floorDiv(p.fromMs, MS_PER_MINUTE))) continue
        if (Aging.stateOf(p.fromMs, sinceMs).percent != Aging.stateOf(p.fromMs, atMs).percent) return true
    }
    return false
}

/**
 * The border of [land] along [others] (land it touches), as lines merged where they meet: the borders of [others] near
 * that of [land], so no union of them is needed.
 */
private fun edgeOf(
    land: MultiPolygon,
    others: List<MultiPolygon>,
): MultiLineString {
    if (others.isEmpty()) return Geo.FACTORY.createMultiLineString()
    val zone = BufferOp.bufferOp(land.boundary, EDGE_DEGREES)
    val zoneEnv = zone.envelopeInternal
    val merger = LineMerger()
    for (other in others) {
        if (!other.envelopeInternal.intersects(zoneEnv)) continue
        val shared = OverlayNG.overlay(other.boundary, zone, OverlayNG.INTERSECTION, Geo.PRECISION)
        @Suppress("UNCHECKED_CAST")
        merger.add(LinearComponentExtracter.getLines(shared) as Collection<LineString>)
    }
    @Suppress("UNCHECKED_CAST")
    val lines = (merger.mergedLineStrings as Collection<LineString>).filter { it.length > EDGE_DEGREES * 2 }
    return Geo.FACTORY.createMultiLineString(lines.toTypedArray())
}
