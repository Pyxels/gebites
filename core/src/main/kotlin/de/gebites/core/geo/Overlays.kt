package de.gebites.core.geo

import org.locationtech.jts.geom.Geometry
import org.locationtech.jts.geom.PrecisionModel
import org.locationtech.jts.operation.overlayng.OverlayNG
import org.locationtech.jts.operation.union.UnaryUnionOp
import org.locationtech.jts.operation.union.UnionStrategy

/** OverlayNG's [operation] on [a] and [b] on the fixed grid [pm], with [GridNoder] for its own noder: the same, sooner. */
internal fun overlay(
    a: Geometry,
    b: Geometry,
    operation: Int,
    pm: PrecisionModel,
): Geometry = OverlayNG.overlay(a, b, operation, pm, GridNoder(pm))

/** JTS's UnaryUnionNG (the union of all parts of [g] on the grid [pm]) with [overlay]. */
internal fun unaryUnion(
    g: Geometry,
    pm: PrecisionModel,
): Geometry {
    val op = UnaryUnionOp(g)
    op.setUnionFunction(
        object : UnionStrategy {
            override fun union(
                a: Geometry,
                b: Geometry,
            ): Geometry = overlay(a, b, OverlayNG.UNION, pm)

            override fun isFloatingPrecision() = false
        },
    )
    return op.union()
}
