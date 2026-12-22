package de.gebites.core.geo

import org.locationtech.jts.geom.Envelope
import org.locationtech.jts.geom.MultiPolygon
import org.locationtech.jts.geom.Polygon
import org.locationtech.jts.io.WKTReader
import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * A fixed check that [ThinStrips] comes out to the bit the same on every runtime (rule 33: phone and server must agree
 * on who holds land): its steps on a GPS-like shape (jittered, nearly straight runs, an acute spike, a notch, a narrow
 * arm and a hole), its closings (the gaps a claim fills), with which parts are narrow everywhere and which crumbs lie
 * within [CRUMB_GAP_M] of a claim, digested. Core's JVM tests, the app's JVM tests and an instrumented test on a
 * device all compare [digest] with the same expected value. Not used by the game.
 */
object ThinStripsGolden {
    /** In metres. */
    const val LAND_WKT =
        "MULTIPOLYGON (((0 0, 40.13 0.21, 80.07 -0.12, 120.31 0.33, 160.02 0.05, 163.7 -60.4, 178.9 -61.2, " +
            "176.2 0.1, 200.4 1.1, 240.9 -0.7, 280.2 0.4, 330.5 2, 281.1 6.3, 283.4 60.2, 285.1 120.7, " +
            "284.9 180.3, 240.3 199.6, 200.11 200.2, 160.7 199.9, 120.2 200.4, 110.5 150.3, 100.2 199.8, " +
            "80.4 200.1, 40.6 199.7, 1.2 200.3, 0.4 150.6, -0.3 100.2, 0.2 50.1, 0 0), " +
            "(50.3 50.2, 90.7 49.8, 88.1 90.3, 52.2 88.9, 50.3 50.2)))"

    /** A claim over the shape, 8 m in from two of its edges: it leaves strips. */
    const val CLAIM_WKT =
        "MULTIPOLYGON (((8.2 -20, 79.6 -20.2, 150.3 -20.4, 150.7 80.1, 151.1 192.1, 80.2 191.9, 8.7 191.6, 8.4 95.3, " +
            "8.2 -20)))"

    /** Two crumbs beside the claim's left edge: one 5 cm off it, one about 25 cm off. */
    const val CRUMBS_WKT =
        "MULTIPOLYGON (((8.25 50, 8.27 50.6, 8.0 50.3, 8.25 50)), ((8.0 60, 8.05 60.8, 7.6 60.4, 8.0 60)))"

    /** A street 200 m long and 20 m wide at 13°, on which a bevel buffer by 0.2 m comes out empty. */
    const val SLANTED_WKT =
        "MULTIPOLYGON (((-86.19 -71.21, 108.68 -26.23, 113.18 -45.71, -81.69 -90.7, -86.19 -71.21)))"

    fun land(): MultiPolygon = read(LAND_WKT)

    fun crumbs(): MultiPolygon = read(CRUMBS_WKT)

    fun claim(): MultiPolygon = read(CLAIM_WKT)

    /** A digest of the bits of every coordinate of the steps' results, in order. */
    fun digest(): String {
        val land = land()
        val claim = claim()
        val after = ThinStrips.difference(land, claim)
        val near = ThinStrips.grow(claim, STRIP_NEAR_M)
        val reach = Envelope(claim.envelopeInternal).apply { expandBy(STRIP_REACH_M) }
        val results =
            listOf(
                ThinStrips.thin(land, OWN_STRIP_HALF_WIDTH_M),
                ThinStrips.thin(land, RIVAL_STRIP_HALF_WIDTH_M),
                near,
                ThinStrips.created({ land }, after, OWN_STRIP_HALF_WIDTH_M, near, reach),
                ThinStrips.created({ land }, after, RIVAL_STRIP_HALF_WIDTH_M, near, reach),
                ThinStrips.closed(land, OWN_STRIP_HALF_WIDTH_M),
                ThinStrips.closed(after, OWN_STRIP_HALF_WIDTH_M),
                // A slanted street 20 m wide grown by a few centimetres: a bevel buffer that small can collapse
                ThinStrips.grow(read(SLANTED_WKT), ThinStrips.SLACK_M),
            )
        // Whether parts are narrow everywhere, and which crumbs lie within the gap of the claim (grown on the grid)
        val thinParts = checkNotNull(results[0]) { "an opening failed" }
        val polygons = (0 until thinParts.numGeometries).map { thinParts.getGeometryN(it) as Polygon }
        val crumbs = crumbs()
        val grown = (0 until crumbs.numGeometries).map { grow(crumbs.getGeometryN(it) as Polygon, CRUMB_GAP_M) }
        val landNarrow = ThinStrips.narrow(land, OWN_STRIP_HALF_WIDTH_M)
        val wholes = listOf(landNarrow, ThinStrips.narrow(after, RIVAL_STRIP_HALF_WIDTH_M))
        val parts = polygons.map { ThinStrips.narrow(one(it), OWN_STRIP_HALF_WIDTH_M) }
        val answers = wholes + parts + grown.map { ThinStrips.meets(it, claim) }
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteBuffer.allocate(8)
        for (g in results + grown) {
            for (c in checkNotNull(g) { "an opening failed" }.coordinates) {
                for (v in doubleArrayOf(c.x, c.y)) {
                    buf.clear()
                    buf.putLong(java.lang.Double.doubleToRawLongBits(v))
                    digest.update(buf.array())
                }
            }
            digest.update(0)
        }
        for (a in answers) digest.update(if (checkNotNull(a) { "a buffer failed" }) 1 else 2)
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Whether each of [crumbs] lies within [CRUMB_GAP_M] of the claim, as the claim's land would take it. */
    fun crumbsWithinGap(): List<Boolean> {
        val crumbs = crumbs()
        return (0 until crumbs.numGeometries).map {
            ThinStrips.meets(grow(crumbs.getGeometryN(it) as Polygon, CRUMB_GAP_M), claim())
        }
    }

    private fun one(p: Polygon): MultiPolygon = ThinStrips.FACTORY.createMultiPolygon(arrayOf(p))

    private fun grow(
        p: Polygon,
        m: Double,
    ): MultiPolygon = ThinStrips.grow(one(p), m)

    private fun read(wkt: String): MultiPolygon = WKTReader(ThinStrips.FACTORY).read(wkt) as MultiPolygon
}
