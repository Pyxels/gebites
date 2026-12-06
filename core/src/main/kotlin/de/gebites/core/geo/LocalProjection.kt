package de.gebites.core.geo

import de.gebites.core.EARTH_RADIUS_M
import kotlin.math.PI

/**
 * Equirectangular projection to metres around ([lat0], [lon0]). The one transcendental call is a StrictMath
 * cosine, so phones and the server get bit-identical results. Good at running scale; no antimeridian handling.
 */
class LocalProjection(
    val lat0: Double,
    val lon0: Double,
) {
    private val kx = EARTH_RADIUS_M * PI / 180 * StrictMath.cos(lat0 * PI / 180)
    private val ky = EARTH_RADIUS_M * PI / 180

    fun x(lon: Double): Double = (lon - lon0) * kx

    fun y(lat: Double): Double = (lat - lat0) * ky

    fun lon(x: Double): Double = x / kx + lon0

    fun lat(y: Double): Double = y / ky + lat0
}
