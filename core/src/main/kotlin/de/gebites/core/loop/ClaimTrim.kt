package de.gebites.core.loop

import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.geo.Metric
import de.gebites.core.geo.ThinStrips
import org.locationtech.jts.geom.MultiPolygon
import org.locationtech.jts.geom.Polygon

/**
 * A run claims only land at least [MIN_WIDTH_M] wide (rule 2). A detour out and back on the same path closes a chain of
 * lens-shaped slivers and a thin finger, as the two tracks of it cross again and again: they enclose nothing anyone
 * ran around. Loop detection keeps them (a ring is cut nowhere); [of] takes them off the claim as a whole, the same on
 * phone and server ([ThinStrips]: on a fixed grid, without trigonometric functions).
 */
object ClaimTrim {
    /** Land narrower than this is no part of a claim, in metres: as far apart as two GPS tracks of one path lie. */
    const val MIN_WIDTH_M = 20.0

    /** The most a thin part's length squared may be of its area to stay: 1 for a square, 2.4 for a 45 degree corner. */
    private const val STOUT = 2.5

    /** A thin part reaching no farther than this from the wide land is only unevenness of its edge, in metres. */
    private const val UNEVEN_M = 5.0

    /** How often a piece that lost something is looked at again at most. */
    private const val MAX_ROUNDS = 8

    /**
     * [claim] (in degrees, on the grid of [Geo]) without its thin parts, and without the pieces under
     * [LoopTracker.MIN_AREA_M2] it has or falls into; [Geo.EMPTY] when nothing is left.
     *
     * Thin is what an opening by half of [MIN_WIDTH_M] removes. An opening also takes the tips of corners and the
     * unevenness of the edge, which belong to the land: a thin part stays when it is short for its size and does not
     * join two wide pieces ([belongs]). So the claim keeps every coordinate it has away from a cut, and one without
     * thin parts comes back as the same object. An opening reaches a few metres (up to about 14) into the mouth of a
     * finger: such a stub stays, and a neck too short for more than two of them does not count as one. What a cut
     * leaves is looked at again until nothing more goes, so trimming twice is trimming once. When the geometry fails,
     * [claim] as it is.
     */
    fun of(claim: MultiPolygon): MultiPolygon {
        if (claim.isEmpty) return claim
        return try {
            val parts = (0 until claim.numGeometries).map { claim.getGeometryN(it) as Polygon }
            val kept =
                parts.flatMap { part ->
                    // Too small as it is: no need to look at its width
                    if (tooSmall(part)) emptyList() else settled(part)
                }
            when {
                kept.isEmpty() -> Geo.EMPTY

                kept.size == parts.size && kept.indices.all { kept[it] === parts[it] } -> claim

                // Cut one by one, two pieces that touched could now cross by a grid cell
                else -> Geo.clean(Geo.FACTORY.createMultiPolygon(kept.toTypedArray()))
            }
        } catch (e: RuntimeException) {
            claim
        }
    }

    private fun tooSmall(p: Polygon) = Areas.m2(p) < LoopTracker.MIN_AREA_M2

    /** The pieces of [part] that stay, each as [trimmed] leaves it once it finds nothing more to cut. */
    private fun settled(part: Polygon): List<Polygon> {
        val done = ArrayList<Polygon>()
        var open = listOf(part)
        // Two rounds nearly always; each takes land away, so it ends anyway
        repeat(MAX_ROUNDS) {
            open =
                open.flatMap { p ->
                    val left = trimmed(p)
                    if (left.singleOrNull() === p) {
                        done += p
                        emptyList()
                    } else {
                        left.filterNot(::tooSmall)
                    }
                }
        }
        return done + open
    }

    /** What is left of [part] without its thin parts: [part] itself when it has none. Throws when the geometry fails. */
    private fun trimmed(part: Polygon): List<Polygon> {
        val whole = Geo.FACTORY.createMultiPolygon(arrayOf(part))
        val metric = Metric(part.envelopeInternal)
        val land = metric.toMetres(whole)
        val thin = checkNotNull(ThinStrips.thin(land, MIN_WIDTH_M / 2)) { "the opening failed" }
        if (thin.isEmpty) return listOf(part)
        val wide = polygons(ThinStrips.difference(land, thin))
        if (wide.isEmpty()) return emptyList()
        // A small bulge of a thin part is no land of its own: it stays or goes with the thin part
        val mains =
            wide.filter { it.area >= LoopTracker.MIN_AREA_M2 }.ifEmpty { listOf(wide.maxBy { it.area }) }
        val rest = if (mains.size == wide.size) thin else ThinStrips.difference(land, multi(mains))
        val cut = polygons(rest).filterNot { belongs(it, mains) }
        if (cut.isEmpty()) return listOf(part)
        // Grown a little, so the cut takes the thin part up to its very edge and leaves no hairline
        val gone = metric.toDegrees(ThinStrips.grow(multi(cut), ThinStrips.SLACK_M))
        return polygons(Geo.difference(whole, gone))
    }

    /**
     * Whether the thin part [p] is a corner or an uneven edge of one of [mains], not a strip of its own: it meets only
     * that one, and it is stout, no finger: the square of how far it reaches from there is at most [STOUT] times its
     * area (it may always reach [UNEVEN_M], and never more than [MIN_WIDTH_M]). That keeps the tips of corners down to
     * 45 degrees whole.
     */
    private fun belongs(
        p: Polygon,
        mains: List<Polygon>,
    ): Boolean {
        val box = p.envelopeInternal
        // Most thin parts are specks along an uneven edge
        if (mains.size == 1 && box.width * box.width + box.height * box.height <= UNEVEN_M * UNEVEN_M) return true
        val grown = ThinStrips.grow(multi(listOf(p)), ThinStrips.SLACK_M)
        val contact =
            mains
                .filter { it.envelopeInternal.intersects(grown.envelopeInternal) }
                .map { ThinStrips.intersection(grown, it) }
                .filterNot { it.isEmpty }
                .singleOrNull() ?: return false
        return ThinStrips.within(p, contact, Math.sqrt(STOUT * p.area).coerceIn(UNEVEN_M, MIN_WIDTH_M))
    }

    private fun polygons(g: MultiPolygon): List<Polygon> =
        (0 until g.numGeometries).map { g.getGeometryN(it) as Polygon }

    private fun multi(ps: List<Polygon>): MultiPolygon = ThinStrips.FACTORY.createMultiPolygon(ps.toTypedArray())
}
