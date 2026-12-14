package org.locationtech.jts.operation.buffer

import org.locationtech.jts.geom.Geometry
import org.locationtech.jts.geom.PrecisionModel
import org.locationtech.jts.noding.ScaledNoder
import org.locationtech.jts.noding.snapround.SnapRoundingNoder

/**
 * gebites' way into JTS's package-private [BufferBuilder] (hence this package): a buffer on the fixed grid [precision]
 * with a snap-rounding noder from the start, as `BufferOp` does only after its unrounded first try failed. So every
 * device takes the same, robust path, and `BufferOp`'s fallbacks (one picks a grid with `Math.log` and `Math.pow`)
 * never run. Used by `de.gebites.core.geo.ThinStrips` only. Should the app ever be minified, R8 must keep this class in
 * JTS's package (it does by default: it only moves classes where access allows).
 */
object GridBuffer {
    fun buffer(
        g: Geometry,
        distance: Double,
        params: BufferParameters,
        precision: PrecisionModel,
    ): Geometry {
        val builder = BufferBuilder(params)
        builder.setWorkingPrecisionModel(precision)
        builder.setNoder(ScaledNoder(SnapRoundingNoder(PrecisionModel(1.0)), precision.scale))
        return builder.buffer(g, distance)
    }
}
